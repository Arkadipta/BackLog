// Records the app's baseline and startup profiles, and benchmarks them (8.5).
// It drives the app from outside with UiAutomator, so it's a test module of its
// own. 8.5's Notes say how to run both.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.backlog.baselineprofile"
    compileSdk {
        version = release(libs.versions.androidCompileSdk.get().toInt()) {
            minorApiLevel = libs.versions.androidCompileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // An emulator's times are noisy, so Macrobenchmark refuses one unless told
        // otherwise. Here they're only compared with each other.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }
    targetProjectPath = ":androidApp"
}

baselineProfile {
    useConnectedDevices = true
    skipBenchmarksOnEmulator = false
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.junit4)
}

// These runs install the app over whatever is there and uninstall it afterwards,
// with its tasks. So they must be pointed at an emulator, never left to pick a
// device: a phone may be plugged in.
val emulatorOnly by tasks.registering {
    val serial = providers.environmentVariable("ANDROID_SERIAL")
    doLast {
        if (!serial.getOrElse("").startsWith("emulator-")) {
            throw GradleException(
                "This uninstalls BackLog and its tasks when it's done, so it runs on an emulator only. " +
                    "Set ANDROID_SERIAL, for example ANDROID_SERIAL=emulator-5554.",
            )
        }
    }
}
tasks.matching { it.name.startsWith("connected") }.configureEach { dependsOn(emulatorOnly) }
